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
    var title: String, place: String, notes: String
    /// The id shown with a calendar event, only to change an event in a calendar through an account.
    var uid = ""
    /// As the call has them.
    var from: String, to: String
    var span: When.Span
    /// The weekday of the source, when the date is another one, and the days it can be, as dates.
    var said = "", days: [String] = []
    /// What is there at that time. Nil when nobody looked.
    var clashes: [String]?, again = false
    var doubtful: Bool { !days.isEmpty }
}

/// What a call of `calendar_add` comes to: every event with its day, before anything is written. The model reads the dates, and code checks
/// them: a weekday that the source names has to be the one of the date. Otherwise the person says which day it is.
@Observable final class EventPlan: Equatable {
    nonisolated static func == (a: EventPlan, b: EventPlan) -> Bool { a === b }
    nonisolated static let most = 40

    private(set) var events: [PlannedEvent]
    /// The days that the person picked, by event.
    private(set) var picks: [Int: String] = [:]
    private let now: Date, calendar: Calendar
    /// What is in the calendar between two moments. Nil when Caboose cannot read it or it did not answer in time.
    typealias Look = @Sendable (Date, Date) async -> [Occurrence]?
    private let there: Look?

    init(_ a: Arguments, now: Date = .now, calendar: Calendar = .current, there: Look? = nil) throws {
        self.now = now; self.calendar = calendar; self.there = there
        let all = Self.calls(a)
        guard all.count <= Self.most else { throw ToolFault("\(Self.most) events at most go into one call. Add the others with another one.") }
        events = []
        for (i, e) in all.enumerated() {
            let title = CalendarRead.flat(e.text("title"), 200), from = e.text("start"), to = e.text("end")
            guard !title.isEmpty else { throw ToolFault("An event has no title. Nothing was added.") }
            guard let span = When.Span(from, to, calendar: calendar) else { throw ToolFault("I could not read the time \"\(from.prefix(60))\" of \"\(title)\". Use 2026-12-19T21:40. Nothing was added.") }
            guard !events.contains(where: { $0.title == title && $0.span == span }) else { continue }
            var p = PlannedEvent(id: i, title: title, place: CalendarRead.flat(e.text("location"), 200), notes: String(MailText.clean(e.text("notes")).prefix(1_000)), uid: CalendarRead.flat(e.text("uid"), 120), from: from, to: to, span: span)
            let word = CalendarRead.flat(e.text("weekday"), 30), want = Weekday.named(word)
            if !want.isEmpty, let d = Self.day(from), !want.contains(Self.plain.component(.weekday, from: d)) { p.said = word; p.days = others(d, want) }
            events.append(p)
        }
        guard !events.isEmpty else { throw ToolFault("There was no event to add.") }
        events.sort { $0.span.start < $1.span.start }
    }

    /// The events of a call: those of the list, or the one that stands by itself.
    private static func calls(_ a: Arguments) -> [Arguments] {
        let given = a.json.fields?.first { $0.key == "events" }?.value
        // Small models also send the list as a string.
        let list = given?.items ?? given?.text.flatMap { JSON.parse($0)?.items } ?? []
        return list.isEmpty ? (a.text("title").isEmpty && a.text("start").isEmpty ? [] : [a]) : list.compactMap { Arguments($0.encoded) }
    }

    // MARK: The day

    /// A date is the same day everywhere, so it is counted without a time zone.
    nonisolated private static let plain: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = .gmt; return c }()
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
    /// How many events wait for a day.
    var open: Int { events.count { $0.doubtful && picks[$0.id] == nil } }
    /// Moves an event to one of its days, with its end.
    func pick(_ id: Int, _ day: String) {
        guard let i = events.firstIndex(where: { $0.id == id }), events[i].days.contains(day), let was = Self.day(events[i].from), let now = Self.day(day) else { return }
        let by = Self.plain.dateComponents([.day], from: was, to: now).day!
        func moved(_ s: String) -> String { Self.day(s).flatMap { Self.plain.date(byAdding: .day, value: by, to: $0) }.map { Self.iso($0) + s.dropFirst(10) } ?? s }
        let from = moved(events[i].from), to = moved(events[i].to)
        guard let span = When.Span(from, to, calendar: calendar) else { return }
        events[i].from = from; events[i].to = to; events[i].span = span
        events[i].clashes = nil; events[i].again = false
        picks[id] = day
        Task { await look(i) }
    }

    // MARK: What is there

    /// Looks at the calendar for every event. After the first look that gives nothing, the others are not tried: a calendar that did not
    /// answer would hold each of them as long.
    func look() async {
        for i in events.indices { guard await look(i) else { return } }
    }
    /// False when nothing was read.
    @discardableResult private func look(_ i: Int) async -> Bool {
        let s = events[i].span, range = s.range(calendar)
        guard let there, let all = await there(range.lowerBound, range.upperBound) else { return false }
        // The person may have picked another day meanwhile.
        guard events.indices.contains(i), events[i].span == s else { return true }
        let same = all.filter { $0.allDay == s.allDay && $0.begin == range.lowerBound && $0.title.caseInsensitiveCompare(events[i].title) == .orderedSame }
        events[i].again = !same.isEmpty
        events[i].clashes = all.filter { Self.clashes(s, range, $0) && !same.contains($0) }.map { e in
            CalendarRead.flat(e.title.isEmpty ? "(no title)" : e.title, 80) + (e.repeatUnread ? " (\(CalendarRead.unreadRepeatMark))" : "") + (e.allDay ? ", all day" : ", \(time(e.begin)) to \(time(e.end))")
        }
        return true
    }
    /// A whole day leaves room for what has a time. What is marked as free or was declined is in nobody's way.
    nonisolated private static func clashes(_ s: When.Span, _ range: Range<Date>, _ e: Occurrence) -> Bool {
        !e.free && !e.repeatUnreadNotice && e.answer != .declined && e.begin < range.upperBound && e.end > range.lowerBound && (e.allDay || !s.allDay)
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
    func when(_ e: PlannedEvent) -> String {
        let s = e.span, same = calendar.isDate(s.start, inSameDayAs: s.end)
        if s.allDay { return (same ? day(s.start) : "\(day(s.start)) to \(day(s.end))") + ", all day" }
        return "\(day(s.start)), \(time(s.start)) to \(same ? "" : day(s.end) + ", ")\(time(s.end))"
    }
    /// What a person should know of an event. The first is a question when its day is open.
    func notes(_ e: PlannedEvent) -> [String] {
        var l: [String] = []
        if e.doubtful, picks[e.id] == nil { l.append("The source says \(e.said), but the date is a \(Self.day(e.from).map { $0.formatted(Date.FormatStyle(timeZone: .gmt).weekday(.wide)) } ?? "different day"). Which day is it?") }
        if e.from.count > 16, let here = When.date(String(e.from.prefix(16)), zone: calendar.timeZone), here != e.span.start, let d = Self.day(e.from) { l.append("Where it is: \(day(d, Self.plain)), \(e.from.dropFirst(11).prefix(5))") }
        if e.again { l.append("This is already in your calendar.") }
        if let c = e.clashes, !c.isEmpty { l.append("At the same time: " + c.prefix(3).joined(separator: "; ") + (c.count > 3 ? "; \(c.count - 3) more" : "")) }
        if e.span.range(calendar).upperBound <= now { l.append("This is over.") }
        return l
    }
    var title: String { events.count == 1 ? "Add this to your calendar?" : "Add \(events.count) events to your calendar?" }
    static let blind = "Clashes are not shown, because Caboose could not read your calendar."
    /// All of the card in words, for a notification and for VoiceOver.
    var summary: String {
        ([title] + events.map { e in ([e.title, when(e), e.place, e.notes].filter { !$0.isEmpty } + notes(e)).joined(separator: "\n") } + (looked ? [] : [Self.blind])).joined(separator: "\n")
    }
    /// What a step says that it does, without a look at the calendar.
    static func about(_ a: Arguments) -> String {
        let all = calls(a)
        func when(_ e: Arguments) -> String { When.Span(e.text("start"), e.text("end"))?.words() ?? e.text("start") }
        if all.count > 1 { return "Add \(all.count) events\n" + all.map { "\($0.text("title")), \(when($0))" }.joined(separator: "\n") }
        let e = all.first ?? a
        return ["Add \"\(e.text("title"))\" on \(when(e))", e.text("location")].filter { !$0.isEmpty }.joined(separator: "\n")
    }

    /// The call with the days that the person picked.
    func settled(_ a: Arguments) -> Arguments {
        guard !picks.isEmpty else { return a }
        func one(_ e: PlannedEvent) -> JSON {
            let fields: [JSON.Field] = [("title", e.title), ("start", e.from), ("end", e.to), ("location", e.place), ("notes", e.notes), ("uid", e.uid)].filter { !$0.1.isEmpty }.map { .init($0.0, .string($0.1)) }
            return .object(fields)
        }
        var top: [JSON.Field] = events.count == 1 ? (one(events[0]).fields ?? []) : [.init("events", .array(events.map(one)))]
        if !a.text("calendar").isEmpty { top.append(.init("calendar", .string(a.text("calendar")))) }
        return Arguments(JSON.object(top).encoded) ?? a
    }

    // MARK: The tool

    nonisolated private static let fields: [(String, String)] = [
        ("title", "Event title"), ("start", "Start, local ISO time. Only the date for a whole day. With an offset like +09:00 for a time in another time zone"), ("end", "End, local ISO time (optional)"),
        ("location", "Where (optional)"), ("notes", "Notes, such as what to bring (optional)"), ("weekday", "The weekday that the source names beside the date, word for word. Leave out when it names none")]
    nonisolated static let schema: JSON = {
        // The fields are not listed twice: a small window has no room for it.
        let list = JSON.obj(("type", .string("array")), ("description", .string("Several events in one call, each an object with title, start and the other fields above. Use it in place of them")), ("items", .obj(("type", .string("object")))))
        return .obj(("type", .string("object")), ("properties", .object(fields.map { .init($0.0, .obj(("type", .string("string")), ("description", .string($0.1)))) } + [.init("events", list)])))
    }()
    /// For a small window: the fields of most events. A call with the others is still read.
    nonisolated static let lean: JSON = .obj(("type", .string("object")), ("properties", .object(["title", "start", "end", "location"].map { .init($0, .obj(("type", .string("string")))) }
        + [.init("events", .obj(("type", .string("array")), ("items", .obj(("type", .string("object"))))))])))
    nonisolated static let name = "calendar_add"
    nonisolated static let description = "Only for the user's calendar. When they ask to add something to a folder or a trip, use folder. Add events to the user's calendar. Several go into one call with events. Times are local, like 2026-12-19T21:40. Give calendar only if the user names one, and uid only to change an event in a calendar through an account. Never guess a day they did not name: look in their mail first."
    static func settle(_ a: Arguments, _ c: ToolContext) async throws -> Settled {
        let look = c.calendars?.there(off: c.calendarsOff) ?? CalendarRead.there(off: c.calendarsOff)
        let p = try EventPlan(a, there: look)
        await p.look()
        return Settled(arguments: a, question: p.summary, plan: p)
    }
}

nonisolated extension When.Span {
    /// From its first to its last moment. A whole day goes to the start of the next one.
    func range(_ calendar: Calendar) -> Range<Date> { allDay ? start..<max(start, calendar.date(byAdding: .day, value: 1, to: calendar.startOfDay(for: end))!) : start..<end }
}
