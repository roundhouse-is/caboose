import Foundation

/// Whether the person is free at the time that `calendar_read` was asked for, in words for the model. Models that had to work it out from the
/// list said no to a free hour because of what comes after it. The Android app does the same, and both read `asked-time.json`.
nonisolated enum AskedTime {
    /// A longer time than this is a look at a day, not at a time of it.
    private static let most = 16 * 3600.0
    private static let time = Finder(#"\d[T ]\d{2}:\d{2}"#)
    static let shut = "Caboose may not read the calendars of this phone."
    static let none = "no calendar was read."
    static let unread = "a calendar was not read in full."
    /// Calendars that wait for a yes of the person. One that they switched off is their choice, and nothing is said of it.
    static let phone = "the calendars of this phone"
    static let mail = "the calendar of a mail account"

    /// True when `w`, made of `from` and `to`, is a time of the day and not whole days.
    static func asked(_ from: String, _ to: String, _ w: CalendarRead.Window) -> Bool {
        !w.cut && time.hit(from) && time.hit(to) && w.to > w.from && w.to.timeIntervalSince(w.from) <= most
    }
    /// The days around `w`, which are read and listed, so that what comes next is known.
    static func days(_ w: CalendarRead.Window, _ c: Calendar) -> CalendarRead.Window {
        CalendarRead.Window(from: c.startOfDay(for: w.from), to: c.date(byAdding: .day, value: 1, to: c.startOfDay(for: w.to.addingTimeInterval(-0.001)))!)
    }

    /// How the line of `unseen` begins. A chat that has it is not told again.
    static let unseen = "Caboose cannot see "
    /// The line that the app itself puts under an answer when `line` said free. Models that were asked to say it left it out. `names` are calendars that wait for a yes.
    static func unseen(_ line: String, _ names: [String]) -> String {
        names.isEmpty || line.contains(" is taken: ") || !line.components(separatedBy: ". ")[0].hasSuffix(" is free") ? ""
            : unseen + names.joined(separator: " or ") + ", so it left that out."
    }

    /// `rows` are the entries of `days`. `gap` says why a calendar that is on was not read in full, and is empty when all were. Only then a time
    /// is called free.
    static func words(_ rows: [FactRow], gap: String, _ from: Moment, _ to: Moment) -> String {
        func day(_ d: Day) -> String { FactCards.dayWords(Moment(d, 0).date(.gmt), nil) }
        func at(_ t: Moment) -> String { (t.day == from.day ? "" : day(t.day) + " ") + String(format: "%02d:%02d", t.minute / 60, t.minute % 60) }
        let span = "\(at(from)) to \(at(to)) on \(day(from.day))"
        let busy = rows.filter { !$0.free && $0.kind != "reminder" }
        let timed = busy.enumerated().compactMap { i, r in r.start.count < 16 ? nil : Moment(r.start).map { (i: i, text: r.text, start: $0, end: r.end.count < 16 ? nil : Moment(r.end)) } }.sorted { ($0.start, $0.i) < ($1.start, $1.i) }
        func name(_ r: (i: Int, text: String, start: Moment, end: Moment?)) -> String { "\(at(r.start))\(r.end.map { " to " + at($0) } ?? "") \(r.text)" }
        let taken = timed.filter { r in r.start < to && (r.end.map { $0 > from } ?? (r.start >= from)) }
        let next = timed.first { $0.start >= to }.map { " Next: \(name($0))." } ?? (gap.isEmpty ? " Nothing comes after it that day." : "")
        // An event of the whole day that is marked as busy may take the time. A stay in a folder does not.
        let whole = busy.filter { $0.start.count < 16 }, own = whole.filter { $0.kind == "event" }, beside = whole.filter { $0.kind != "event" }
        func all(_ l: [FactRow]) -> String { l.isEmpty ? "" : " All day: \(l.prefix(3).map(\.text).joined(separator: ", "))." }
        let allDay = all(own + beside)
        if !taken.isEmpty { return "\(span) is taken: \(taken.map(name).joined(separator: ", ")).\(next)\(allDay)" }
        if !gap.isEmpty { return "Nothing was found for \(span), but it is not known to be free: \(gap)\(next)\(allDay)" }
        // Nobody knows how long it takes, until a later entry that has an end is over.
        if let o = timed.last(where: { $0.start < from && $0.end == nil }), !timed.contains(where: { $0.start > o.start && ($0.end.map { $0 <= from } ?? false) }) {
            return "Nothing begins from \(span), but it is not known to be free: nobody wrote when this ends, \(name(o)).\(next)\(allDay)"
        }
        if !own.isEmpty { return "Nothing with a time is on from \(span), but it is not known to be free: this is on all day, \(own.prefix(3).map(\.text).joined(separator: ", ")).\(next)\(all(beside))" }
        return "\(span) is free.\(next)\(allDay)"
    }
}
