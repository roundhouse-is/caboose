import Foundation
import Observation

/// Finds out which weekdays a word can mean, in whatever language a letter is written. 1 is Sunday, as in `Calendar`.
nonisolated enum Weekday {
    private static let languages = ["en", "de", "fr", "es", "it", "nl", "pt", "pl", "cs", "da", "sv", "nb", "fi", "hu", "ro", "tr", "el", "ru", "uk", "ar", "he", "ja", "ko", "zh"]
    private static func plain(_ s: String) -> String { s.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: nil).filter(\.isLetter) }
    private static func table(_ names: (Calendar) -> [[String]]) -> [String: Set<Int>] {
        var out: [String: Set<Int>] = [:]
        for l in languages.map({ Locale(identifier: $0) }) + [.current] {
            var c = Calendar(identifier: .gregorian)
            c.locale = l
            for list in names(c) { for (i, n) in list.enumerated() { out[plain(n), default: []].insert(i + 1) } }
        }
        return out
    }
    private static let long = table { [$0.weekdaySymbols, $0.standaloneWeekdaySymbols] }
    // Two in one `let` ran the first closure twice, seen with Swift in Xcode 27.
    private static let short = table { [$0.shortWeekdaySymbols, $0.shortStandaloneWeekdaySymbols] }

    /// Empty when no word of it is a weekday. A short form can be another day in another language, so there can be several.
    static func named(_ s: String) -> Set<Int> {
        let words = s.split { !$0.isLetter && !$0.isMark }.map { plain(String($0)) }.filter { !$0.isEmpty }
        for w in words { if let d = long[w] { return d } }
        for w in words { if let d = short[w] { return d } }
        // "Thurs", "Donnerst".
        for w in words where w.count > 3 { let d = long.filter { $0.key.hasPrefix(w) }.reduce(into: Set<Int>()) { $0.formUnion($1.value) }; if !d.isEmpty { return d } }
        return []
    }
}
private extension Character { nonisolated var isMark: Bool { unicodeScalars.allSatisfy { $0.properties.generalCategory == .nonspacingMark } } }

/// One event as it will be written, and what speaks against it.
nonisolated struct PlannedEvent: Identifiable, Equatable {
    let id: Int
    /// The title and the note of the source, also while it is private.
    var fullTitle: String, place: String, fullNotes: String
    /// As the call has them, or as they are written after a change on the card.
    var from: String, to: String
    var span: When.Span
    /// The weekday of the source, when the date is another one, and the days it can be, as dates.
    var said = "", days: [String] = []
    /// What is there at that time. Nil when nobody looked.
    var clashes: [String]?, again = false
    /// It is there already, and the call says something new of it: a place, an end, notes.
    var change: EventStep?
    /// Names of what is at the same time.
    var near: [String] = []
    /// The person wants no kind and no reason in the calendar, and what it is called then.
    var hidden = false, cover = EventWords.appointment
    /// Minutes before the start, `EventPlan.none` or `EventPlan.evening`, when the person chose one.
    var reminder: Int?
    /// The person leaves it out, or changed something of it, or picked its day.
    var out = false, edited = false, picked: String?

    /// As it is written.
    var title: String { hidden ? cover : fullTitle }
    var notes: String { hidden ? "" : fullNotes }
    var doubtful: Bool { !days.isEmpty }
    /// It waits for its day.
    var waits: Bool { doubtful && picked == nil && !out }
    /// The written time zone string and resolved zone when supplied separately from `start`.
    var zoneId = "", zone: TimeZone? = nil
    /// The source has no end, so an hour is taken.
    var assumed = false
    /// An event that is there and gets something new is changed as the call says it, so nothing of it can be edited here.
    var fixed: Bool { change != nil && !edited }
}

/// What a call of `calendar_add` comes to: every event with its day, before anything is written. The model reads the dates, and code checks
/// them: a weekday that the source names has to be the one of the date. Otherwise the person says which day it is.
@Observable final class EventPlan: Equatable {
    nonisolated static func == (a: EventPlan, b: EventPlan) -> Bool { a === b }
    nonisolated static let most = 40

    private(set) var events: [PlannedEvent] = []
    /// Events that are there and change, for `calendar_change`, with what stands at their new time.
    let steps: [EventStep]
    private(set) var stepClashes: [Int: [String]] = [:]
    /// Goes up with every change, so that a yes counts only for what the person saw or heard.
    private(set) var revision = 0
    /// It was answered, so nothing changes any more.
    private(set) var closed = false
    private var added: Arguments?
    /// The call, and its events as they came.
    private let asked: Arguments?
    private(set) var given: [Int: PlannedEvent] = [:]
    /// The reminders that the calendar gives new events.
    var usual = UsualReminder()
    /// The name of the calendar, empty where it is not known.
    var into = ""
    nonisolated static let none = -1
    /// At six in the evening of the day before.
    nonisolated static let evening = -2
    /// Only in a change: back to what the calendar gives.
    nonisolated static let own = -3
    /// The field of a call that asks for Private.
    nonisolated static let hide = "hide_title"
    /// The calendar was looked at and did not answer. While a look is under way nothing is said of it.
    private(set) var blinded = false
    let now: Date
    let calendar: Calendar
    /// What is in the calendar between two moments. Nil when Caboose cannot read it or it did not answer in time.
    typealias Look = @Sendable (Date, Date) async -> [Occurrence]?
    private let there: Look?

    nonisolated private static let zoneAliases: [String: String] = [
        "ET": "America/New_York", "CT": "America/Chicago", "MT": "America/Denver", "PT": "America/Los_Angeles",
        "EST": "-05:00", "EDT": "-04:00", "CST": "-06:00", "CDT": "-05:00",
        "MST": "-07:00", "MDT": "-06:00", "PST": "-08:00", "PDT": "-07:00",
        "CET": "+01:00", "CEST": "+02:00", "MEZ": "+01:00", "MESZ": "+02:00",
        "GMT": "UTC", "UTC": "UTC", "Z": "UTC", "BST": "+01:00",
        "JST": "Asia/Tokyo", "AEST": "+10:00", "AEDT": "+11:00",
    ]

    /// Resolves an IANA zone name, common abbreviation (EST, JST, ET, PT) or UTC/GMT offset into a `TimeZone`.
    nonisolated static func resolveZone(_ raw: String, fallback: TimeZone = .current) throws -> TimeZone {
        let z = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !z.isEmpty else { return fallback }
        let mapped = zoneAliases[z.uppercased()] ?? z
        if mapped == "UTC" { return TimeZone(secondsFromGMT: 0)! }
        if let m = mapped.wholeMatch(of: /(?i)(?:UTC|GMT)?\s*([+\-])(\d{1,2})(?::?(\d{2}))?/), let h = Int(m.2) {
            let min = m.3.flatMap { Int($0) } ?? 0
            if h <= 18, min < 60, h < 18 || min == 0, let tz = TimeZone(secondsFromGMT: (h * 60 + min) * (m.1 == "-" ? -60 : 60)) { return tz }
        }
        if let tz = TimeZone(identifier: mapped) { return tz }
        throw ToolFault("I do not know the time zone \"\(z.prefix(60))\". Use its name in the time zone database, or leave it out.")
    }

    init(_ a: Arguments, now: Date = .now, calendar: Calendar = .current, there: Look? = nil) throws {
        self.now = now; self.calendar = calendar; self.there = there; steps = []; asked = a
        let all = Self.calls(a)
        guard all.count <= Self.most else { throw ToolFault("\(Self.most) events at most go into one call. Add the others with another one.") }
        var events: [PlannedEvent] = []
        for (i, e) in all.enumerated() {
            let title = CalendarRead.flat(e.text("title"), 200), from = e.text("start"), to = e.text("end")
            guard !title.isEmpty else { throw ToolFault("An event has no title. Nothing was added.") }
            let rawZone = e.text("zone").trimmingCharacters(in: .whitespacesAndNewlines)
            let zone = rawZone.isEmpty ? nil : try Self.resolveZone(rawZone, fallback: calendar.timeZone)
            var eventCal = calendar
            if from.count > 10, let zone { eventCal.timeZone = zone }
            guard let span = When.Span(from, to, calendar: eventCal) else { throw ToolFault("I could not read the time \"\(from.prefix(60))\" of \"\(title)\". Use 2026-12-19T21:40. Nothing was added.") }
            guard !events.contains(where: { $0.title == title && $0.span == span }) else { continue }
            var p = PlannedEvent(id: i, fullTitle: title, place: CalendarRead.flat(e.text("location"), 200), fullNotes: String(MailText.clean(e.text("notes")).prefix(1_000)), from: from, to: to, span: span)
            p.zoneId = span.allDay ? "" : rawZone
            p.zone = span.allDay ? nil : zone
            let word = CalendarRead.flat(e.text("weekday"), 30), want = Weekday.named(word)
            if !want.isEmpty, let d = Self.day(from), !want.contains(Self.plain.component(.weekday, from: d)) { p.said = word; p.days = others(d, want) }
            p.assumed = Self.guess(span, to, eventCal.timeZone)
            p.hidden = e.json[Self.hide]?.word?.lowercased() == "true"
            p.reminder = try reminder(said: e.json["reminder"]?.word ?? "", p)
            events.append(p)
        }
        guard !events.isEmpty else { throw ToolFault("There was no event to add.") }
        events.sort { $0.span.start < $1.span.start }
        self.events = events; given = Dictionary(events.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
    }

    init(steps: [EventStep], now: Date = .now, calendar: Calendar = .current, there: Look? = nil) { self.now = now; self.calendar = calendar; self.there = there; self.steps = steps; events = []; asked = nil; given = [:] }

    /// The events of a call: those of the list, or the one that stands by itself.
    private static func calls(_ a: Arguments) -> [Arguments] {
        let given = a.json.fields?.first { $0.key == "events" }?.value
        // Small models also send the list as a string.
        let list = given?.items ?? given?.text.flatMap { JSON.parse($0)?.items } ?? []
        return list.isEmpty ? (a.text("title").isEmpty && a.text("start").isEmpty ? [] : [a]) : list.compactMap { Arguments($0.encoded) }
    }

    // MARK: The day

    /// A date is the same day everywhere, so it is counted without a time zone.
    nonisolated static let plain: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = .gmt; return c }()
    nonisolated private static func day(_ iso: String) -> Date? { When.date(String(iso.prefix(10)), zone: .gmt) }
    nonisolated private static func iso(_ d: Date) -> String { let c = plain.dateComponents([.year, .month, .day], from: d); return String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!) }

    /// The date itself, the same date in another year, and the nearest day with that name. None of the others is over.
    private func others(_ d: Date, _ want: Set<Int>) -> [String] {
        let c = Self.plain, here = calendar.dateComponents([.year, .month, .day], from: now), today = c.date(from: here)!
        func fits(_ d: Date?) -> Date? { d.flatMap { want.contains(c.component(.weekday, from: $0)) && $0 >= today ? $0 : nil } }
        let parts = c.dateComponents([.month, .day], from: d)
        let year = [1, -1].lazy.compactMap { n in fits(c.date(byAdding: .year, value: n, to: d).flatMap { c.dateComponents([.month, .day], from: $0) == parts ? $0 : nil }) }.first
        let near = [-1, 1, -2, 2, -3, 3].lazy.compactMap { fits(c.date(byAdding: .day, value: $0, to: d)) }.first
        return WordSearch.unique([d, near, year].compactMap(\.self).map(Self.iso))
    }
    /// Whether the end of `s` is only taken, because `to` names none after the start.
    static func guess(_ s: When.Span, _ to: String, _ zone: TimeZone) -> Bool { !s.allDay && When.date(to, zone: zone).map { $0 > s.start } != true }
    /// How many events wait for a day.
    var open: Int { events.count(where: \.waits) }
    /// Those that are not left out.
    var kept: [PlannedEvent] { events.filter { !$0.out } }
    /// Whether it can be written.
    var ready: Bool { open == 0 && (!steps.isEmpty || !kept.isEmpty) }
    static func days(_ a: String, _ b: String) -> Int { day(a).flatMap { x in day(b).flatMap { plain.dateComponents([.day], from: x, to: $0).day } } ?? 0 }
    static func moved(_ s: String, _ by: Int) -> String { day(s).flatMap { plain.date(byAdding: .day, value: by, to: $0) }.map { iso($0) + s.dropFirst(10) } ?? s }
    /// What `change` made of the events.
    func take(_ next: [PlannedEvent]) { events = next; revision += 1 }

    /// The yes: the call as the card shows it, or nil when it cannot be written yet. From then on nothing changes. With `revision` it counts only
    /// while the card is as it was at that revision, for a yes to words that were spoken before. A second yes gives the same call.
    func add(revision r: Int? = nil) -> Arguments? {
        if let added { return added }
        guard let a = asked, ready, !closed, r == nil || r == revision else { return nil }
        closed = true
        added = settled(a)
        return added
    }
    /// The no.
    func close() { closed = true }

    // MARK: What is there

    /// Looks again for each event whose time or name changed.
    func lookAgain() async { for i in events.indices where events[i].clashes == nil { guard await look(i) else { return } } }
    /// Looks at the calendar for every event. After the first look that gives nothing, the others are not tried: a calendar that did not
    /// answer would hold each of them as long.
    func look() async {
        for i in events.indices { guard await look(i) else { return } }
        for (i, s) in steps.enumerated() {
            guard let n = s.now, n.begin != s.was.begin || n.end != s.was.end || n.allDay != s.was.allDay else { continue }
            guard let all = await there?(n.begin, n.end) else { return }
            let range = n.begin..<n.end
            stepClashes[i] = all.filter { Self.clashes(n.allDay, range, $0) && EventId.key($0) != EventId.key(s.was) }.map(clash)
        }
    }
    /// False when nothing was read.
    @discardableResult private func look(_ i: Int) async -> Bool {
        let s = events[i].span, range = s.range(calendar)
        guard let there, let all = await there(range.lowerBound, range.upperBound) else { blinded = true; return false }
        blinded = false
        // The person may have picked another day meanwhile.
        guard events.indices.contains(i), events[i].span == s else { return true }
        let same = all.filter { $0.allDay == s.allDay && $0.begin == range.lowerBound && $0.title.caseInsensitiveCompare(events[i].title) == .orderedSame }
        events[i].again = !same.isEmpty
        let e = events[i], end = When.date(e.to, zone: calendar.timeZone) != nil ? range.upperBound : nil
        // An event that the person edited is never turned into a change of one that is there.
        events[i].change = e.edited ? nil : same.first { $0.event.facts != nil }.flatMap { o in EventEdits.again(o, place: e.place, notes: e.notes, end: end).map { EventStep(was: o, now: $0, facts: o.event.facts!, all: false) } }
        let near = all.filter { Self.clashes(s.allDay, range, $0) && !same.contains($0) }
        events[i].near = near.map { $0.title.isEmpty ? "another event" : CalendarRead.flat($0.title, 80) }
        events[i].clashes = near.map(clash)
        return true
    }
    func clash(_ e: Occurrence) -> String {
        CalendarRead.flat(e.title.isEmpty ? "(no title)" : e.title, 80) + (e.repeatUnread ? " (\(CalendarRead.unreadRepeatMark))" : "") + (e.allDay ? ", all day" : ", \(time(e.begin)) to \(time(e.end))")
    }
    /// A whole day leaves room for what has a time. What is marked as free or was declined is in nobody's way.
    nonisolated static func clashes(_ allDay: Bool, _ range: Range<Date>, _ e: Occurrence) -> Bool {
        !e.free && !e.repeatUnreadNotice && e.answer != .declined && e.begin < range.upperBound && e.end > range.lowerBound && (e.allDay || !allDay)
    }
    /// Whether the calendar was looked at.
    var looked: Bool { events.allSatisfy { $0.clashes != nil } }

    // MARK: Words

    private func time(_ d: Date) -> String { d.formatted(Date.FormatStyle(timeZone: calendar.timeZone).hour().minute()) }
    private func day(_ d: Date, _ c: Calendar? = nil) -> String {
        let c = c ?? calendar, style = Date.FormatStyle(timeZone: c.timeZone).weekday(.abbreviated).day().month(.abbreviated)
        // A wrong year is easy to miss, so another one is named.
        return d.formatted(c.component(.year, from: d) == calendar.component(.year, from: now) ? style : style.year())
    }
    /// The name of one of the days to choose from.
    func name(_ iso: String) -> String { Self.day(iso).map { day($0, Self.plain) } ?? iso }
    func when(_ e: PlannedEvent) -> String { when(e.span) }
    /// The same for one that is in the calendar.
    func time(_ o: Occurrence) -> String {
        if !o.allDay { return when(start: o.begin, end: o.end, allDay: false) }
        return when(start: o.begin, end: o.end - 43_200, allDay: true)
    }
    private func when(_ s: When.Span) -> String { when(start: s.start, end: s.end, allDay: s.allDay) }
    private func when(start: Date, end: Date, allDay: Bool) -> String {
        let s = (start: start, end: end, allDay: allDay), same = calendar.isDate(s.start, inSameDayAs: s.end)
        if s.allDay { return (same ? day(s.start) : "\(day(s.start)) to \(day(s.end))") + ", all day" }
        return "\(day(s.start)), \(time(s.start)) to \(same ? "" : day(s.end) + ", ")\(time(s.end))"
    }
    /// What a person should know of an event. The first is a question when its day is open.
    func notes(_ e: PlannedEvent) -> [String] {
        var l: [String] = []
        if e.waits { l.append("The source says \(e.said), but the date is a \(Self.day(e.from).map { $0.formatted(Date.FormatStyle(timeZone: .gmt).weekday(.wide)) } ?? "different day"). Which day is it?") }
        if let z = e.zone, z.secondsFromGMT(for: e.span.start) != calendar.timeZone.secondsFromGMT(for: e.span.start) {
            var zCal = calendar; zCal.timeZone = z
            l.append("Where it is: \(day(e.span.start, zCal)), \(When.clock(zCal.component(.hour, from: e.span.start), zCal.component(.minute, from: e.span.start)))")
        } else if e.from.count > 16, let here = When.date(String(e.from.prefix(16)), zone: calendar.timeZone), here != e.span.start, let d = Self.day(e.from) { l.append("Where it is: \(day(d, Self.plain)), \(e.from.dropFirst(11).prefix(5))") }
        if e.again, e.change == nil { l.append("This is already in your calendar.") }
        if let s = e.change { l += CalendarChange.checks(s) }
        if e.change == nil { l += same(e.clashes) }
        if e.span.range(calendar).upperBound <= now { l.append("This is over.") }
        return l
    }
    func same(_ c: [String]?) -> [String] {
        guard let c, !c.isEmpty else { return [] }
        return ["At the same time: " + c.prefix(3).joined(separator: "; ") + (c.count > 3 ? "; \(c.count - 3) more" : "")]
    }
    /// What the source leaves open. It is no reason to stop, so it stands below without a lamp.
    func gaps(_ e: PlannedEvent) -> [String] {
        if e.again || e.span.allDay { return [] }
        return [e.assumed ? Self.noEnd : "", e.place.isEmpty ? Self.noPlace : ""].filter { !$0.isEmpty }
    }
    static let noEnd = "No end is given, so it is 1 hour.", noPlace = "No place is given."
    /// What to look at before a change. The first after the words, see `CalendarChange.words`.
    func checks(_ i: Int) -> [String] { CalendarChange.checks(steps[i]) + same(stepClashes[i]) }
    /// Whether an event that is there changes and has other people. Who lets Caboose add events by itself was never told that they may get a mail.
    var tells: Bool { events.contains { ($0.change?.facts.guests ?? 0) > 0 } }
    /// Every event is there, and the call says nothing new of it.
    var idle: Bool { !events.isEmpty && events.allSatisfy { $0.again && $0.change == nil } }
    static let already = "Already in the calendar"
    static let out = "Taken out of your calendar again"
    /// The same where events that were there had changed.
    static let before = "Your calendar is as it was before"
    static let toldBefore = "Done, but the user took it back: the calendar is as it was before."
    /// The same while something that was done to the events before still stands: `made` is what the step did to them.
    static func back(_ made: [EventBack]) -> String { made.contains { $0.how == .changed } ? stepBack : (made.count == 1 ? "The event is" : "\(made.count) events are") + inside }
    /// A series that was put back. The days that were changed alone went with it, and nothing of them is kept.
    static let bare = "The series is back, without the days that were changed alone"
    static let stepBack = "This change is taken back"
    private static let inside = " back in your calendar"
    /// Whether the result of a step says what became of its Undo.
    static func isBack(_ s: String) -> Bool { s.hasPrefix(out) || [before, stepBack, bare].contains(s) || s.hasSuffix(inside) }
    /// The same for the receipt when only some of them are, with the names of those that stay where the call tells them.
    static func out(but names: [String]) -> String { "\(out), but not \(names.isEmpty ? "all of them" : names.formatted(.list(type: .or).locale(Locale(identifier: "en_GB")))). What was changed or deleted since is left alone. Ask here to take out what is left." }
    /// What the model reads then.
    static func out(_ n: Int, of all: Int, but names: [String]) -> String { "Added, but the user took \(n) of \(all) out of the calendar again." + (names.isEmpty ? "" : " Left alone, maybe changed or deleted since: \(names.joined(separator: ", ")).") }
    var nothing: String { "\(Self.already), so nothing was added: \(events.map(\.title).joined(separator: ", "))." }
    var title: String {
        if !steps.isEmpty { return CalendarChange.ask(steps) }
        let kept = kept.isEmpty ? events : kept, changes = kept.compactMap(\.change), new = kept.count - changes.count
        if changes.isEmpty { return kept.count == 1 ? "Add this to your calendar?" : "Add \(kept.count) events to your calendar?" }
        return new == 0 ? CalendarChange.ask(changes) : "Add \(new == 1 ? "1 event" : "\(new) events") to your calendar and change \(changes.count) that \(changes.count == 1 ? "is" : "are") there?"
    }
    static let blind = "Clashes are not shown, because Caboose could not read your calendar."
    static func at(_ e: PlannedEvent) -> String { e.place.isEmpty ? "" : "At \(e.place)" }
    /// All of the card in words, for a notification and for VoiceOver.
    var summary: String {
        ([title] + (kept.isEmpty ? events : kept).map { e in ((e.change.map { [e.title] + CalendarChange.words($0, time) } ?? [e.title, when(e), Self.at(e), e.notes, reminded(e)].filter { !$0.isEmpty } + gaps(e)) + notes(e)).joined(separator: "\n") }
            + steps.enumerated().map { i, s in ([CalendarRead.flat(s.was.title, 200)] + CalendarChange.words(s, time) + checks(i)).joined(separator: "\n") } + (looked ? [] : [Self.blind])).joined(separator: "\n")
    }
    /// What a step says that it does, without a look at the calendar.
    static func about(_ a: Arguments) -> String {
        let all = calls(a)
        func when(_ e: Arguments) -> String { When.Span(e.text("start"), e.text("end"))?.words() ?? e.text("start") }
        if all.count > 1 { return "Add \(all.count) events\n" + all.map { "\($0.text("title")), \(when($0))" }.joined(separator: "\n") }
        let e = all.first ?? a
        return ["Add \"\(e.text("title"))\" on \(when(e))", e.text("location")].filter { !$0.isEmpty }.joined(separator: "\n")
    }

    /// The call as the card shows it.
    func settled(_ a: Arguments) -> Arguments {
        events.contains { $0.edited || $0.out || $0.hidden } ? call(kept, a) : a
    }
    /// A call with only `events`, into the same calendar.
    func call(_ events: [PlannedEvent], _ a: Arguments) -> Arguments {
        func one(_ e: PlannedEvent) -> JSON {
            let fields: [JSON.Field] = [("title", e.title), ("start", e.from), ("end", e.to), ("location", e.place), ("notes", e.notes), ("zone", e.zoneId)].filter { !$0.1.isEmpty }.map { .init($0.0, .string($0.1)) }
            // The title and the note are the private ones by now, also when the person gave it a name of their own.
            return .object(fields + (e.reminder.map { [.init("reminder", $0 == Self.none ? .string("none") : $0 == Self.evening ? .string("evening") : .int($0))] } ?? []))
        }
        var top: [JSON.Field] = events.count == 1 ? (one(events[0]).fields ?? []) : [.init("events", .array(events.map(one)))]
        if !a.text("calendar").isEmpty { top.append(.init("calendar", .string(a.text("calendar")))) }
        return Arguments(JSON.object(top).encoded) ?? a
    }

    // MARK: The tool

    nonisolated private static let fields: [(String, String)] = [
        ("title", "Event title"), ("start", "Wall-clock start as written, like 2026-12-19T21:40, or only the date for all day. Keep the written hour when passing zone"), ("end", "Only from the source, also when it says how long. Never guess it: leave it out. For all day the last day. A flight's end takes its own UTC offset"),
        ("location", "Address, room or online link, from the source or the signature under it"), ("notes", "Notes, such as what to bring (optional)"), ("weekday", "The weekday that the source names beside the date, word for word. Leave out when it names none"),
        ("zone", "IANA name (America/New_York, Asia/Tokyo) or abbreviation (EST, JST, ET, PT) only when the source places the event abroad or gives another zone's time. Code converts the time"),
        ("reminder", "Only when the user asks to be reminded of this event, in place of reminder_add: how long before like 1 hour, evening before, or a time like 08:00. Leave it out when they name no reminder")]
    nonisolated static let schema: JSON = {
        // The fields are not listed twice: a small window has no room for it.
        let list = JSON.obj(("type", .string("array")), ("description", .string("Several events in one call, each an object with title, start and the other fields above. Use it in place of them")), ("items", .obj(("type", .string("object")))))
        return .obj(("type", .string("object")), ("properties", .object(fields.map { .init($0.0, .obj(("type", .string("string")), ("description", .string($0.1)))) } + [.init(hide, .obj(("type", .string("boolean")), ("description", .string("True only when the user asks to keep the event private or its title hidden from others. Then it is called Appointment, without the notes")))), .init("events", list)])))
    }()
    /// For a small window: the fields of most events. A call with the others is still read.
    nonisolated static let lean: JSON = .obj(("type", .string("object")), ("properties", .object(["title", "start", "end", "location", "reminder"].map { .init($0, .obj(("type", .string("string")))) }
        + [.init(hide, .obj(("type", .string("boolean"))))]
        + [.init("events", .obj(("type", .string("array")), ("items", .obj(("type", .string("object"))))))])))
    nonisolated static let name = "calendar_add"
    /// How the line begins that tells the model of a changed card. It is not for the person.
    nonisolated static let saved = "Saved as it stands above, not as in the call, since the user changed this on the card"
    nonisolated static let description = "Only for the user's calendar. When they ask to add something to a folder or a trip, use folder. Add events to the user's calendar, all of them in one call, each with its place and end from the source. A search shows only a part of a mail, so read the mail first: the place is often in its signature. An event that is there takes the new place, end or notes. Times are local, like 2026-12-19T21:40. Give calendar only if the user names one. Never guess a day they did not name: look in their mail first."
    nonisolated static let readFirst = "Nothing was added yet. An event has no place, and the mails were only searched, which shows a part of each. Read them with email_read, since the place is often at the end or in the signature, then call this again with all events."

    /// Whether the mail behind an event without a place was found and not read. Asked once in a turn, so a mail without a place holds nothing up.
    nonisolated static func unread(_ tool: String, _ a: Arguments, _ before: [Step]) -> Bool {
        guard tool == name, (a.json["events"]?.items ?? [a.json]).contains(where: { ($0["location"]?.text ?? "").isBlank }) else { return false }
        func did(_ n: String) -> [Step] { before.filter { $0.tool == n } }
        return did("email_search").contains { $0.state == .done && $0.result.contains("ewest first") } && did("email_read").isEmpty && did(name).isEmpty
    }

    /// What the model has to look at before the person is asked, or nil. Told once in a turn, so it never stands in the way of what the person wants.
    static func first(_ tool: String, _ a: Arguments, _ before: [Step], _ c: ToolContext) async -> String? {
        // A call that went back for its day or its time is no earlier look at the day, see `ActCheck`.
        guard tool == name, !before.contains(where: { $0.tool == name && $0.corrected == nil }) else { return nil }
        if unread(tool, a, before) { return readFirst }
        guard let there = c.calendars?.there(off: c.calendarsOff) ?? CalendarRead.there(off: c.calendarsOff), let p = try? EventPlan(a) else { return nil }
        var kin: [Occurrence] = []
        for e in p.events {
            let begin = e.span.range(p.calendar).lowerBound, day = p.calendar.startOfDay(for: begin)
            guard let all = await there(day, day + 86_400) else { return nil }
            if let k = EventEdits.kin(e.title, begin, all, p.calendar), !kin.contains(k) { kin.append(k) }
        }
        guard !kin.isEmpty else { return nil }
        return "\(notYet) On the same day there is already:\n" + kin.map { "- \(CalendarRead.flat($0.title, 80)), \(p.time($0)) {id: \(EventId.of($0))}" }.joined(separator: "\n")
            + "\nWhen the user means that event, change it with calendar_change. When it is another one, call this again with all events."
    }

    /// The change that a call to add is when it is about an event that the `steps` have put in just now, see `EventEdits.corrects`. Nil for any other.
    static func corrects(_ a: Arguments, _ steps: [Step], _ c: ToolContext) async -> JSON? {
        // The name it was given and the one since a change, which an Undo of that change takes away again.
        let made = Set(steps.filter { $0.state == .done && ($0.tool == name || $0.tool == CalendarChange.name) && !$0.result.hasPrefix(notYet) }.flatMap { $0.result.matches(of: /\{id: ([^}]+)\}/).flatMap { [String($0.1), EventId.now(String($0.1))] } })
        guard !made.isEmpty, let there = c.calendars?.there(off: c.calendarsOff) ?? CalendarRead.there(off: c.calendarsOff), let p = try? EventPlan(a), p.events.count == 1, let e = p.events.first else { return nil }
        let time = e.span.range(p.calendar), day = p.calendar.startOfDay(for: time.lowerBound)
        guard let all = await there(day, day + 86_400), let o = EventEdits.corrects(e.title, time, allDay: e.span.allDay, all, made: made, p.calendar) else { return nil }
        let stamp = Date.ISO8601FormatStyle(timeZone: p.calendar.timeZone).year().month().day().dateTimeSeparator(.standard).time(includingFractionalSeconds: false)
        let words: [(String, String)] = [("id", EventId.of(o)), ("start", time.lowerBound.formatted(stamp)), ("end", e.assumed ? "" : time.upperBound.formatted(stamp)), ("location", e.place), ("notes", e.notes)]
        return .obj(("changes", .array([.object(words.filter { !$0.1.isEmpty }.map { .init($0.0, .string($0.1)) })])))
    }
    /// The events that `steps` wrote, a line for each with the name that calendar_change takes.
    nonisolated static func did(_ steps: [Step]) -> String {
        let events = steps.filter { $0.state == .done && ($0.tool == name || $0.tool == CalendarChange.name) && !$0.result.hasPrefix(notYet) }
            .flatMap { $0.result.split(separator: "\n").filter { $0.hasPrefix("- ") && $0.contains("{id: ") && $0.contains("}") }.map(String.init) }
        let reminders = steps.filter { $0.state == .done && $0.tool == "reminder_add" }
            .map { "- " + $0.result.prefix { $0 != "\n" }.replacing("Added the reminder ", with: LiveText.reminder) }.filter { $0.hasPrefix("- " + LiveText.reminder) }
        return (events + reminders).joined(separator: "\n")
    }
    /// A change sets no reminder, and small models ask for one that nobody named.
    nonisolated static let noReminder = "\nNo reminder was set with it. Say so only when the user asked for one."

    /// What `first` asks for takes steps of its own: a look at a few mails, the call again and the answer.
    static func rounds(_ tool: String, _ result: String, _ round: Int) -> Int { tool == name && result.hasPrefix(notYet) ? round + 5 : 0 }
    /// How a result begins that sends the call back: it is a step that is done, and no act.
    nonisolated static let notYet = "Nothing was added yet."

    static func settle(_ given: Arguments, _ c: ToolContext) async throws -> Settled {
        let a = await MapPlaces.named(given)
        let look = c.calendars?.there(off: c.calendarsOff) ?? CalendarRead.there(off: c.calendarsOff)
        let p = try EventPlan(a, there: look)
        if let t = try? c.calendars?.target(a, off: c.calendarsOff) { p.into = t.calendar.name; p.usual = t.calendar.usual ?? UsualReminder() } else { p.into = await Phone.calendarName() }
        await p.look()
        if p.idle { throw NothingToDo(message: p.nothing) }
        return Settled(arguments: a, question: p.summary, plan: p)
    }
}

nonisolated extension When.Span {
    /// From its first to its last moment. A whole day goes to the start of the next one.
    func range(_ calendar: Calendar) -> Range<Date> { allDay ? start..<max(start, calendar.date(byAdding: .day, value: 1, to: calendar.startOfDay(for: end))!) : start..<end }
}
